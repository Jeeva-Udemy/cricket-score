package com.example.cricketscorer.sync

import android.content.Context
import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.stats.AllMatchesMerger
import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.MatchPlayers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Every match from every phone, for Player Stats, Rankings, Dashboard and Player Profiles.
 *
 * Matches come from [MatchArchive]. Each is downloaded once and kept as a file on this phone
 * (outside the database, so Match History and the team's shared data are untouched); later only
 * new or changed matches are fetched. That also makes the numbers available without internet.
 */
object AllMatches {

    /** One download at a time. Reading ([snapshot]) never waits for it. */
    private val refreshLock = Mutex()
    private val diskLock = Mutex()
    @Volatile private var cloud: Map<String, BackupSnapshot>? = null
    @Volatile private var deleted: Set<String> = emptySet()
    @Volatile private var lastRefresh = 0L

    private fun keyOf(m: MatchEntity) = TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)
    private fun dir(context: Context) = File(context.filesDir, "all_matches").apply { mkdirs() }

    /** This phone's matches plus everything downloaded so far. No network. */
    suspend fun snapshot(repository: CricketRepository, context: Context): BackupSnapshot = withContext(Dispatchers.IO) {
        val others = loadFromDisk(context)
        val all = AllMatchesMerger.merge(repository.getFullBackupSnapshot(), others, deleted, ::keyOf)
        all.copy(lineups = MatchPlayers.effective(all, picks(all)))
    }

    /** An Admin just deleted this match: out of the numbers now, not after the next download. */
    suspend fun forget(context: Context, key: String) {
        loadFromDisk(context) // reads the older deleted ones first
        deleted = deleted + key
    }

    /** One match by its key, from what is on this phone; null = not here. */
    suspend fun onPhone(repository: CricketRepository, context: Context, key: String): BackupSnapshot? = withContext(Dispatchers.IO) {
        loadFromDisk(context)[key] ?: key.substringBefore('_').toLongOrNull()
            ?.let { at -> repository.getMatchesCreatedAt(at).firstOrNull { keyOf(it) == key } }
            ?.let { repository.getSnapshotForMatch(it.matchId) }
    }

    private suspend fun picks(all: BackupSnapshot): Map<Long, Lineup> {
        val saved = MatchPlayersHub.cached()
        return all.matches.mapNotNull { m -> saved[keyOf(m)]?.let { m.matchId to it } }.toMap()
    }

    /** For "Who's playing?" of [match], which may be brand new (no ball bowled yet). */
    suspend fun suggestion(repository: CricketRepository, context: Context, match: MatchEntity): MatchPlayers.Suggestion {
        val all = snapshot(repository, context)
        val same = all.matches.firstOrNull { keyOf(it) == keyOf(match) }
        val withIt = if (same != null) all else all.copy(matches = all.matches + match)
        return withContext(Dispatchers.Default) {
            MatchPlayers.suggestion(withIt, picks(withIt), (same ?: match).matchId)
        }
    }

    /**
     * Fetches what's new. Returns null when up to date, otherwise a message for the user (the
     * numbers then show what is on this phone). Does nothing when it already ran in the last
     * 5 minutes, unless [force] (pull to refresh).
     */
    suspend fun refresh(repository: CricketRepository, context: Context, force: Boolean): String? = refreshLock.withLock {
        if (!force && System.currentTimeMillis() - lastRefresh < 5 * 60_000L) return null
        withContext(Dispatchers.IO) {
            val known = loadFromDisk(context).toMutableMap()
            val index = withTimeoutOrNull(20_000L) { runCatching { MatchArchive.versions() } }
                ?: return@withContext OFFLINE
            val versions = index.getOrElse { e ->
                return@withContext if (e.message.orEmpty().contains("PERMISSION_DENIED")) BLOCKED else OFFLINE
            }
            val folder = dir(context)
            deleted = versions.filter { it.deleted }.map { it.key }.toSet()
            File(folder, DELETED_FILE).writeText(deleted.joinToString("\n"))

            // Not needed: matches this phone has itself, at least as far on as the archive.
            val mine = AllMatchesMerger.progressByKey(repository.getFullBackupSnapshot(), ::keyOf)
            val wanted = versions.filter { v ->
                val own = mine[v.key]
                !v.deleted && (own == null || v.progress.isAheadOf(own))
            }
            val wantedFiles = wanted.associateBy { fileName(it) }
            folder.listFiles().orEmpty()
                .filter { it.name != DELETED_FILE && it.name !in wantedFiles }
                .forEach { it.delete() }
            known.keys.retainAll(wanted.map { it.key }.toSet())
            cloud = known.toMap()

            var failed = 0
            wanted.filter { !File(folder, fileName(it)).exists() }.chunked(6).forEach { batch ->
                coroutineScope {
                    batch.map { v ->
                        async {
                            v to withTimeoutOrNull(30_000L) { runCatching { MatchArchive.payload(v.key) }.getOrNull() }
                        }
                    }.awaitAll()
                }.forEach { (v, json) ->
                    val match = json?.let { runCatching { BackupSerializer.fromJson(it) }.getOrNull() }
                    if (match == null) failed++ else {
                        File(folder, fileName(v)).writeText(json)
                        known[v.key] = match
                    }
                }
                cloud = known.toMap()
            }
            lastRefresh = System.currentTimeMillis()
            if (failed > 0) "$failed match(es) couldn't be downloaded. Pull down to try again." else null
        }
    }

    private fun fileName(v: MatchArchive.Version) = "${v.key}@${v.updatedAt}.json"

    private suspend fun loadFromDisk(context: Context): Map<String, BackupSnapshot> = diskLock.withLock {
        cloud?.let { return it }
        val folder = dir(context)
        deleted = File(folder, DELETED_FILE).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }?.toSet().orEmpty()
        // Several at a time: with many matches this is what the first start waits for.
        val loaded = coroutineScope {
            folder.listFiles().orEmpty().filter { it.name.endsWith(".json") }.map { file ->
                async(Dispatchers.Default) {
                    runCatching { file.name.substringBefore('@') to BackupSerializer.fromJson(file.readText()) }
                        .onFailure { file.delete() } // half-written file: fetched again next time
                        .getOrNull()
                }
            }.awaitAll()
        }.filterNotNull().toMap()
        cloud = loaded
        loaded
    }

    private const val DELETED_FILE = "deleted.txt"
    private const val OFFLINE = "Couldn't get the other phones' matches. Check your internet and pull down to refresh."
    private const val BLOCKED = "Firebase is blocking the other phones' matches. Publish firestore.rules in the Firebase console."
}
