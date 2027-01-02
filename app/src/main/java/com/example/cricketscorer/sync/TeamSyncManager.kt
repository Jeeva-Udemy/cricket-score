package com.example.cricketscorer.sync

import com.example.cricketscorer.data.isTest
import android.content.Context
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.CloudDeviceIdStore
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.DeviceMatchRoleStore
import com.example.cricketscorer.data.RecentPlayersStore
import com.example.cricketscorer.data.RoomStore
import com.example.cricketscorer.data.TeamRole
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.stats.MergeBook
import com.example.cricketscorer.stats.NameFixer
import com.example.cricketscorer.stats.PlayerDirectory
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.stats.PlayerMergeResolver
import com.example.cricketscorer.stats.RemovedPlayers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Team Sharing sync logic, shared by Home (automatic, on app open) and the Share Data page
 * ("Sync now").
 *  - pull: every phone whose mobile number is a team member downloads what's been published
 *    and merges it in (never deletes local data; duplicates are skipped) — this is what makes
 *    a freshly installed phone "automatically show all the data".
 *  - publish: Admin / Manager phones upload their matches and squads. Only matches that
 *    changed since the last upload are sent.
 */
class TeamSyncManager(
    private val repository: CricketRepository,
    private val context: Context
) {

    data class SyncResult(val downloaded: Int, val added: Int, val updated: Int, val published: Int) {
        fun describe(): String {
            val parts = mutableListOf<String>()
            if (added > 0) parts += "$added new match(es)"
            if (updated > 0) parts += "$updated updated match(es)"
            if (published > 0) parts += "$published match(es) uploaded"
            return if (parts.isEmpty()) "Everything is up to date." else parts.joinToString(", ") + "."
        }
    }

    /** Role of this phone: root admin login, else whatever the team list says for its number. */
    suspend fun effectiveRole(): TeamRole? {
        if (UserProfileStore.isAdminSession(context)) return TeamRole.ADMIN
        val mobile = UserProfileStore.get(context).mobile
        if (mobile.isBlank()) return null
        // Online: ask the team list and remember the answer. Offline: use the last answer.
        return runCatching { TeamHub.getMember(mobile)?.role }
            .onSuccess { UserProfileStore.setCachedRole(context, it) }
            .getOrElse { UserProfileStore.cachedRole(context) }
    }

    /**
     * Makes sure the logged-in number is in the team list (as User if it's new — see
     * [TeamHub.registerMember]). Done once per number and email; retried on the next app open when the
     * phone was offline at login.
     */
    suspend fun registerIfNeeded() {
        val profile = UserProfileStore.get(context)
        if (!UserProfileStore.isLoggedIn(context)) return
        // Phones that registered before emails were kept in the team list send theirs once.
        val emailKnown = profile.email.isBlank() || UserProfileStore.registeredEmail(context) == profile.email
        if (UserProfileStore.registeredMobile(context) == profile.mobile && emailKnown) return
        val role = TeamHub.registerMember(profile.mobile, profile.name, profile.email)
        UserProfileStore.setCachedRole(context, role)
        UserProfileStore.setRegistered(context, profile.mobile, profile.email)
    }

    /**
     * Pull to refresh: uploads what this phone has, downloads what the others have. Returns null
     * when all is well, otherwise a message for the user. [force] = false is the quiet version
     * run when a screen opens; it only looks for new matches of other phones.
     */
    suspend fun refreshEverything(force: Boolean): String? {
        if (force) {
            withTimeoutOrNull(30_000L) {
                runCatching { registerIfNeeded() }
                runCatching { sync(effectiveRole()) }
                if (effectiveRole() == TeamRole.ADMIN) runCatching { collectFromCloud() }
                runCatching { archiveChanged() }
            }
        } else {
            withTimeoutOrNull(15_000L) { runCatching { syncMerges(effectiveRole()) } }
        }
        withTimeoutOrNull(10_000L) { runCatching { MatchPlayersHub.refresh() } }
        return AllMatches.refresh(repository, context, force)
    }

    // ---------- Admin archive: every match from every phone ----------

    /** Uploads every local match that changed since this phone last archived it. Any role. */
    suspend fun archiveChanged() = archiveLock.withLock {
        val all = repository.getFullBackupSnapshot(BackupDataScope.MATCH)
        val inningsByMatch = all.innings.groupBy { it.matchId }
        val ballCount = all.ballEvents.groupingBy { it.inningsId }.eachCount()
        for (match in all.matches) {
            val innings = inningsByMatch[match.matchId].orEmpty().sortedBy { it.inningsNumber }
            val balls = innings.sumOf { ballCount[it.inningsId] ?: 0 }
            archiveLocked(match, innings, balls)
        }
    }

    /**
     * Admin phones only: adds matches that phones with an older app version already have in the
     * cloud (see [MatchArchive.collect]). The first run reads everything, later runs only changes.
     */
    suspend fun collectFromCloud() = archiveLock.withLock {
        val startedAt = System.currentTimeMillis()
        // 10 minute overlap: phone clocks differ a little, and looking twice is harmless.
        val since = UserProfileStore.lastCloudCollect(context)?.minus(10 * 60_000L)
        val names = runCatching { TeamHub.memberNames() }.getOrDefault(emptyMap())
        MatchArchive.collect(since) { names[it].orEmpty() }
        UserProfileStore.setLastCloudCollect(context, startedAt) // only reached when all went well
    }

    /** Archives one match while it is being scored: at most every 2 minutes, and always when it
     *  ends (opening the app catches up on anything left). Never throws. */
    suspend fun archiveMatchNow(matchId: Long) {
        runCatching {
            archiveLock.withLock {
                val snapshot = repository.getSnapshotForMatch(matchId)
                val match = snapshot.matches.firstOrNull() ?: return
                if (match.isTest) return
                val now = System.currentTimeMillis()
                if (!match.isCompleted && now - (lastArchived[matchId] ?: 0L) < ARCHIVE_EVERY_MS) return
                archiveLocked(match, snapshot.innings.sortedBy { it.inningsNumber }, snapshot.ballEvents.size)
                lastArchived[matchId] = now
            }
        }
    }

    /**
     * Another phone's match that isn't finished in the copy here: takes over the copy in the
     * all-phones history when that is further on, so it doesn't stay "Not finished" on this phone.
     * Never touches a match this phone scores. Never throws.
     */
    suspend fun updateUnfinishedCopies() {
        val me = CloudDeviceIdStore.getDeviceId(context)
        val oldest = System.currentTimeMillis() - 7 * 24 * 60 * 60_000L
        runCatching { repository.getFullBackupSnapshot(BackupDataScope.MATCH).matches }.getOrDefault(emptyList())
            .filter {
                !it.isCompleted && !it.isTest && it.shareCode == null && it.createdAt > oldest &&
                    it.isFromAnotherPhone(me) && !DeviceMatchRoleStore.isTakenOver(context, it.matchId)
            }
            .forEach { m ->
                runCatching {
                    val key = TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)
                    val newest = withTimeoutOrNull(15_000L) { MatchArchive.fetch(key) } ?: return@runCatching
                    // Adds nothing unless it has more balls or is finished.
                    repository.importSharedSnapshot(newest, BackupDataScope.MATCH)
                }
            }
    }

    private suspend fun archiveLocked(
        match: com.example.cricketscorer.data.MatchEntity,
        innings: List<com.example.cricketscorer.data.InningsEntity>,
        balls: Int
    ) {
        if (balls == 0) return
        val key = TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)
        val fp = matchFingerprint(match, innings, balls)
        if (UserProfileStore.archivedFingerprints(context)[key] == fp) return
        MatchArchive.upload(
            key, repository.getSnapshotForMatch(match.matchId),
            CloudDeviceIdStore.getDeviceId(context), UserProfileStore.get(context)
        )
        UserProfileStore.setArchivedFingerprints(
            context, UserProfileStore.archivedFingerprints(context) + (key to fp)
        )
    }

    private fun publisherId(): String =
        UserProfileStore.get(context).mobile.ifBlank { "device-" + CloudDeviceIdStore.getDeviceId(context).take(8) }

    /** Full sync for [role]: publish (if allowed) then pull. */
    suspend fun sync(role: TeamRole?, fullPull: Boolean = false): SyncResult {
        if (role == null) return SyncResult(0, 0, 0, 0)
        val published = if (role.canPublish) publishChanged() else 0
        val result = pull(fullPull).copy(published = published)
        runCatching { syncMerges(role) }
        runCatching { applyNameFixes(always = result.downloaded > 0) }
        runCatching { applyRemovals(always = result.downloaded > 0) }
        return result
    }

    // ---------- "Merge players": the same on every phone and on the web page ----------

    /**
     * Sends this phone's merges and reverts to the shared list and takes over everyone else's.
     * Throws when offline; the next app open, refresh or merge tries again.
     */
    suspend fun syncMerges(role: TeamRole?) {
        if (role == null) return
        // The list starts with everything the team has merged so far, so fetch that first.
        if (role.canPublish && !PlayerMergeHub.isStarted()) pull()
        mergeLock.withLock {
            val local = repository.getPlayerMerges()
            val pending = PlayerMergeHub.parseReverts(UserProfileStore.pendingReverts(context))
            val shared = PlayerMergeHub.sync(local, pending, role.canPublish) ?: return
            val (remove, add) = MergeBook.changes(local, shared.merges)
            repository.deletePlayerMerges(remove)
            if (add.isNotEmpty()) repository.addPlayerMerges(add)
            val left = PlayerMergeHub.parseReverts(UserProfileStore.pendingReverts(context)) - pending.toSet()
            UserProfileStore.setPendingReverts(context, revertsJson(left))
        }
    }

    /**
     * Saves "from is to" for players: combined names, a renamed player, a guest from another team.
     * If "to" was itself combined into someone before (a rename taken back), that is undone first,
     * otherwise the two would point at each other. Follow with [syncMergesNow].
     */
    suspend fun linkPlayers(rows: List<PlayerMergeEntity>): List<Long> {
        if (rows.isEmpty()) return emptyList()
        val targets = rows.map { PlayerIdentity.key(it.toName, it.toTeam) }.toSet()
        val back = repository.getPlayerMerges().filter {
            val source = PlayerIdentity.key(it.fromName, it.fromTeam)
            source in targets && source != PlayerIdentity.key(it.toName, it.toTeam)
        }
        if (back.isNotEmpty()) revertMerges(back.map { it.mergeId })
        // Later than any revert made just now, so the same link can be made again.
        val at = System.currentTimeMillis() + 1
        return repository.addPlayerMerges(rows.map { it.copy(mergeId = 0, createdAt = at) })
    }

    // ---------- "Update names in all matches" ----------

    /**
     * Corrects the names in this phone's own matches and teams with the shared list. [always] =
     * also when the list hasn't changed, because older matches may just have come in.
     */
    suspend fun applyNameFixes(always: Boolean = false) {
        val book = NameFixHub.read()
        if (book.fixes.isEmpty()) return
        val isNew = UserProfileStore.appliedNameFixes(context) != book.version
        if (!isNew && !always) return
        nameLock.withLock {
            val before = repository.getFullBackupSnapshot()
            repository.applyNames(before, withContext(Dispatchers.Default) { NameFixer.apply(before, book.fixes) })
            if (isNew) {
                val right = book.fixes.map { it.to }
                RecentPlayersStore.removeNames(context, book.fixes.map { it.from } - right.toSet())
                RecentPlayersStore.addNames(context, right)
            }
            UserProfileStore.setAppliedNameFixes(context, book.version)
        }
    }

    /** Takes players an Admin deleted out of this phone's saved teams. */
    suspend fun applyRemovals(always: Boolean = false) {
        val book = RemovedPlayersHub.read()
        if (book.players.isEmpty() || (!always && UserProfileStore.appliedRemovals(context) == book.version)) return
        nameLock.withLock {
            val before = repository.getFullBackupSnapshot(BackupDataScope.SQUAD)
            repository.applyNames(before, RemovedPlayers.apply(before, book.players, repository.getPlayerMerges()))
            UserProfileStore.setAppliedRemovals(context, book.version)
        }
    }

    /**
     * Admin: deletes a player: profile, photo, and the place in every saved team, for everyone.
     * Someone who was only ticked as playing is taken off those matches too. Scorecards stay as they
     * are, so a player who batted, bowled or fielded in one is still listed with those numbers.
     * Null = done, else what went wrong.
     */
    suspend fun deletePlayer(player: PlayerDirectory.Player): Throwable? = scope.async {
        runCatching {
            check(effectiveRole() == TeamRole.ADMIN) { "Only an Admin can do this." }
            val merges = repository.getPlayerMerges()
            val resolver = PlayerMergeResolver(merges)
            val removed = RemovedPlayers.Entry(player.name, player.team, System.currentTimeMillis())
            // First: this one needs internet, so without it nothing is half deleted.
            withTimeoutOrNull(20_000L) { RemovedPlayersHub.add(removed) } ?: error("offline")
            // Combined players can have a second profile that isn't shown.
            (PlayerProfileHub.all().filter { resolver.resolve(it.name, it.team).key == player.key }.map { it.id } + listOfNotNull(player.profile?.id))
                .distinct().forEach { PlayerProfileHub.delete(it) }
            NameFixHub.changeSquads { RemovedPlayers.apply(it, listOf(removed), merges) }
            if (!RemovedPlayers.inScorecards(player.stats)) {
                MatchPlayersHub.refresh()
                val matches = AllMatches.snapshot(repository, context).matches.associateBy { TeamHub.matchKey(it.createdAt, it.teamAName, it.teamBName) }
                MatchPlayersHub.cached().forEach { (key, old) ->
                    val m = matches[key] ?: return@forEach
                    val a = RemovedPlayers.fromLineup(old.teamA, m.teamAName, removed, merges)
                    val b = RemovedPlayers.fromLineup(old.teamB, m.teamBName, removed, merges)
                    if (a != old.teamA || b != old.teamB) MatchPlayersHub.save(key, a, b).await()
                }
            }
            RecentPlayersStore.removeNames(context, listOf(player.name))
            applyRemovals(always = true)
        }.exceptionOrNull()
    }.await()

    /** How many of the matches got the new names, and why it stopped, if it did. */
    data class NamesResult(val updated: Int, val left: Int, val error: Throwable? = null)

    /**
     * Admin: writes the chosen names into every copy of every match. Goes on when the screen is
     * closed. Matches that couldn't be reached are remembered and done the next time.
     */
    suspend fun updateNames(items: List<NameFixer.Item>, onProgress: (done: Int, of: Int) -> Unit): NamesResult = scope.async {
        var updated = 0
        val error = runCatching {
            check(effectiveRole() == TeamRole.ADMIN) { "Only an Admin can do this." }
            val matches = AllMatches.snapshot(repository, context).matches
            val keyById = matches.associate { it.matchId to TeamHub.matchKey(it.createdAt, it.teamAName, it.teamBName) }
            linkPlayers(items.mapNotNull { it.link })
            syncMerges(TeamRole.ADMIN)
            val book = NameFixHub.add(items.map { it.fix })
            var left = UserProfileStore.pendingNameFixes(context) + items.flatMap { it.matches }.mapNotNull { keyById[it] }
            UserProfileStore.setPendingNameFixes(context, left)

            val all = left.toList()
            val deviceId = CloudDeviceIdStore.getDeviceId(context)
            all.forEachIndexed { i, key ->
                onProgress(i, all.size)
                val done = withTimeoutOrNull(30_000L) { runCatching { NameFixHub.rewriteMatch(key, book.fixes, deviceId) }.isSuccess } ?: false
                if (done) {
                    updated++
                    left = left - key
                    UserProfileStore.setPendingNameFixes(context, left)
                }
            }
            onProgress(all.size, all.size)
            NameFixHub.rewriteSquads(book.fixes)
            NameFixHub.rewriteLineups(book.fixes, matches.associateBy { keyById.getValue(it.matchId) })
            renameProfiles(items)
            applyNameFixes(always = true)
            AllMatches.refresh(repository, context, force = true)
        }.exceptionOrNull()
        NamesResult(updated, UserProfileStore.pendingNameFixes(context).size, error)
    }.await()

    /** A profile that still carries the old name gets the new one, unless that player has a profile already. */
    private suspend fun renameProfiles(items: List<NameFixer.Item>) {
        val resolver = PlayerMergeResolver(repository.getPlayerMerges())
        val old = items.map { it.id }.toSet()
        val profiles = PlayerProfileHub.all()
        profiles.filter { PlayerIdentity.key(it.name, it.team) in old }.forEach { p ->
            val person = resolver.resolve(p.name, p.team)
            if (profiles.none { it.id != p.id && PlayerIdentity.key(it.name, it.team) == person.key })
                PlayerProfileHub.rename(p.id, person.name, person.team)
        }
    }

    /** Right after a merge or revert. Finishes even if the screen is closed. False = not online now. */
    suspend fun syncMergesNow(): Boolean = scope.async {
        withTimeoutOrNull(20_000L) { runCatching { syncMerges(effectiveRole()) }.isSuccess } ?: false
    }.await()

    /** Deletes these merges here and remembers it, so no other phone brings them back. */
    suspend fun revertMerges(mergeIds: List<Long>) {
        val now = System.currentTimeMillis()
        mergeLock.withLock {
            val rows = repository.getPlayerMerges().filter { it.mergeId in mergeIds }
            val old = PlayerMergeHub.parseReverts(UserProfileStore.pendingReverts(context))
            UserProfileStore.setPendingReverts(context, revertsJson(old + rows.map {
                MergeBook.Revert(it.fromName, it.fromTeam, it.toName, it.toTeam, maxOf(now, it.createdAt))
            }))
            repository.deletePlayerMerges(mergeIds)
        }
    }

    private fun revertsJson(list: List<MergeBook.Revert>): String = JSONArray(list.map {
        JSONObject().put("fromName", it.fromName).put("fromTeam", it.fromTeam)
            .put("toName", it.toName).put("toTeam", it.toTeam).put("at", it.at)
    }).toString()

    suspend fun pull(full: Boolean = false): SyncResult {
        val startedAt = System.currentTimeMillis()
        // 10 minute overlap guards against phone clocks being slightly off; importing the
        // same data twice is harmless (duplicates are skipped).
        val since = if (full) null else UserProfileStore.lastTeamSync(context)?.minus(10 * 60_000L)
        val snapshots = TeamHub.fetchSince(since)
        var added = 0
        var updated = 0
        snapshots.forEach { snap ->
            val r = repository.importSharedSnapshot(snap, BackupDataScope.BOTH)
            added += r.matchesAdded
            updated += r.matchesUpdated
            RecentPlayersStore.addNames(context, snap.players.map { it.name })
        }
        UserProfileStore.setLastTeamSync(context, startedAt)
        return SyncResult(snapshots.size, added, updated, 0)
    }

    /** Uploads every local match whose content changed since this phone last uploaded it. */
    suspend fun publishChanged(): Int = publishLock.withLock { publishChangedLocked() }

    private suspend fun publishChangedLocked(): Int {
        val publisher = publisherId()
        val all = repository.getFullBackupSnapshot(BackupDataScope.BOTH)
        val done = UserProfileStore.publishedFingerprints(context).toMutableMap()
        var count = 0

        val squadsFp = fingerprintSquads(all)
        if (done["__squads"] != squadsFp && all.squads.isNotEmpty()) {
            TeamHub.publishSquads(
                BackupSnapshot(emptyList(), emptyList(), emptyList(), all.squads, all.players, all.playerMerges),
                publisher
            )
            done["__squads"] = squadsFp
        }

        val inningsByMatch = all.innings.groupBy { it.matchId }
        val ballCountByInnings = all.ballEvents.groupingBy { it.inningsId }.eachCount()
        for (match in all.matches) {
            val innings = inningsByMatch[match.matchId].orEmpty().sortedBy { it.inningsNumber }
            val balls = innings.sumOf { ballCountByInnings[it.inningsId] ?: 0 }
            if (balls == 0) continue // nothing scored yet — not worth sharing
            val key = TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)
            val fp = matchFingerprint(match, innings, balls)
            if (done[key] == fp) continue
            val snapshot = repository.getSnapshotForMatch(match.matchId).copy(playerMerges = all.playerMerges)
            // An unfinished match may have been continued on another phone while this one was
            // off — never put this phone's older copy over it (the next download updates it).
            if (!match.isCompleted && runCatching {
                    MatchArchive.hasNewer(key, MatchArchive.lastBallAt(snapshot), CloudDeviceIdStore.getDeviceId(context))
                }.getOrDefault(false)
            ) continue
            TeamHub.publishMatch(key, snapshot, publisher)
            done[key] = fp
            count++
        }
        UserProfileStore.setPublishedFingerprints(context, done)
        return count
    }

    private fun matchFingerprint(
        match: com.example.cricketscorer.data.MatchEntity,
        innings: List<com.example.cricketscorer.data.InningsEntity>,
        balls: Int
    ): String =
        "${match.isCompleted}|${match.resultSummary}|${match.currentInningsNumber}|$balls|" +
            innings.joinToString(",") { "${it.inningsNumber}:${it.totalRuns}/${it.wickets}/${it.completedOvers}.${it.ballsThisOver}" }

    /**
     * Publishes ONE match to the team page right now (if it changed since the last upload).
     * Called (debounced) by the scoring screen so the web History page and other phones see
     * the 2nd innings and the final result as soon as scoring happens, instead of only when
     * someone happens to reopen Home. Only Admin / Manager phones publish. Never throws.
     */
    suspend fun publishMatchNow(matchId: Long) {
        runCatching {
            val roleCanPublish = UserProfileStore.isAdminSession(context) ||
                UserProfileStore.cachedRole(context)?.canPublish == true
            publishLock.withLock {
                val snapshot = repository.getSnapshotForMatch(matchId)
                val match = snapshot.matches.firstOrNull() ?: return
                if (match.isTest) return
                // 2nd-innings fix (web History / Dashboard): in a Room the 2nd innings is scored
                // on the OTHER phone (the batting side's), which is often a plain "User" phone
                // that never published — so team_matches kept the 1st-innings-only copy, and
                // once the room moved on to its next match (overwriting liveMatches/{room}) the
                // web page fell back to that stale copy. A phone that is itself a member of
                // the match's room may now publish that room match too.
                val inThisRoom = match.shareCode != null &&
                    RoomStore.getActiveRoom(context)?.roomCode == match.shareCode
                // A phone that took over a team match (the original one died) must finish the
                // team's copy too, whatever this person's role.
                val tookOverTeamMatch = !roleCanPublish && !inThisRoom &&
                    DeviceMatchRoleStore.isTakenOver(context, matchId) &&
                    TeamHub.matchExists(TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName))
                if (!roleCanPublish && !inThisRoom && !tookOverTeamMatch) return
                val innings = snapshot.innings.sortedBy { it.inningsNumber }
                val balls = snapshot.ballEvents.size
                if (balls == 0) return
                val key = TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)
                val fp = matchFingerprint(match, innings, balls)
                val done = UserProfileStore.publishedFingerprints(context).toMutableMap()
                if (done[key] == fp) return
                TeamHub.publishMatch(
                    key,
                    snapshot.copy(playerMerges = repository.getPlayerMerges()),
                    publisherId()
                )
                done[key] = fp
                UserProfileStore.setPublishedFingerprints(context, done)
            }
        }
    }

    private fun fingerprintSquads(s: BackupSnapshot): String =
        (s.squads.map { "${it.squadId}:${it.teamName}" }.sorted() +
            s.players.map { "${it.squadId}:${it.name}" }.sorted() +
            s.playerMerges.map { "${it.fromName}>${it.toName}" }.sorted()).hashCode().toString()

    companion object {
        /** One upload at a time, so the fingerprint map is never overwritten by a racing job. */
        private val publishLock = Mutex()
        private val archiveLock = Mutex()
        private val mergeLock = Mutex()
        private val nameLock = Mutex()
        private val lastArchived = ConcurrentHashMap<Long, Long>()
        private const val ARCHIVE_EVERY_MS = 2 * 60_000L
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val pending = ConcurrentHashMap<Long, Job>()

        /**
         * Debounced "publish this match soon". Runs on an app-level scope (not the scoring
         * ViewModel's), so leaving the scoring screen right after the last ball does not cancel
         * the upload of the final result.
         */
        fun schedulePublish(manager: TeamSyncManager, matchId: Long, delayMs: Long = 3_000L) {
            pending.remove(matchId)?.cancel()
            val job = scope.launch {
                delay(delayMs)
                manager.publishMatchNow(matchId)
                manager.archiveMatchNow(matchId)
            }
            pending[matchId] = job
            job.invokeOnCompletion { pending.remove(matchId, job) }
        }
    }
}
