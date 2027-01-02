package com.example.cricketscorer.sync

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.os.Build
import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.stats.AllMatchesMerger
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import java.util.Date

/**
 * Admin's "All phones" match history: every phone uploads every match it has, whatever the
 * person's role. (team_matches only ever holds what Admins / Managers shared with the team.)
 *
 *  match_index/{matchKey}    small summary — what the Admin list shows
 *  match_archive/{matchKey}  the full match (innings, balls, squads), fetched when opened
 *
 * One document per match however many phones have it: a copy is only written when it is
 * further on than the stored one, or comes from the phone that wrote it before.
 * The "All phones" list is for Admins; Player Stats, Rankings, Dashboard and Player Profiles use
 * the same matches for everyone's numbers (see [AllMatches]).
 */
object MatchArchive {

    private fun db() = FirebaseFirestore.getInstance()
    private fun index() = db().collection("match_index")
    private fun data() = db().collection("match_archive")

    data class Entry(
        val key: String,
        val teamA: String,
        val teamB: String,
        val totalOvers: Int,
        val createdAt: Long,
        val isCompleted: Boolean,
        val result: String?,
        val innings: List<CloudSync.LiveInnings>,
        val isShared: Boolean,
        /** Who created the match; blank for matches older than this feature. */
        val enteredBy: String,
        val uploadedByName: String,
        val uploadedByMobile: String,
        val phoneModel: String,
        val updatedAtMs: Long
    )

    /** Time of the last ball in [snapshot] — how "far on" a copy of a match is. */
    fun lastBallAt(snapshot: BackupSnapshot): Long = snapshot.ballEvents.maxOfOrNull { it.timestamp } ?: 0L

    /** Should a copy from this phone replace the stored one? Kept free of Firestore for clarity. */
    internal fun shouldWrite(
        storedDevice: String?, stored: AllMatchesMerger.Progress,
        myDevice: String, mine: AllMatchesMerger.Progress, createdHere: Boolean = false
    ): Boolean = storedDevice == null || storedDevice == myDevice ||
        // Collected from the cloud without knowing the phone: the phone itself knows better.
        (createdHere && storedDevice.startsWith(COLLECTED) && !stored.isAheadOf(mine)) ||
        mine.isAheadOf(stored)

    suspend fun upload(
        key: String,
        snapshot: BackupSnapshot,
        deviceId: String,
        profile: UserProfileStore.Profile,
        phoneModel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val match = snapshot.matches.firstOrNull() ?: return
        val progress = AllMatchesMerger.progressOf(snapshot)
        val summary = mapOf(
            "teamA" to match.teamAName,
            "teamB" to match.teamBName,
            "totalOvers" to match.totalOvers,
            "createdAt" to match.createdAt,
            "isCompleted" to match.isCompleted,
            "result" to match.resultSummary,
            "isShared" to (match.shareCode != null),
            "innings" to snapshot.innings.sortedBy { it.inningsNumber }.map {
                mapOf(
                    "number" to it.inningsNumber,
                    "team" to it.battingTeam,
                    "runs" to it.totalRuns,
                    "wickets" to it.wickets,
                    "overs" to "${it.completedOvers}.${it.ballsThisOver}",
                    "superOver" to it.isSuperOver
                )
            },
            "enteredBy" to match.enteredBy.orEmpty(),
            "uploadedByName" to profile.name,
            "uploadedByMobile" to profile.mobile,
            "phoneModel" to phoneModel,
            "deviceId" to deviceId,
            "lastBallAt" to progress.lastBallAt,
            "balls" to progress.balls,
            "consistent" to progress.consistent,
            "updatedAtMillis" to updatedAt,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        val payload = BackupSerializer.toJson(snapshot)
        db().runTransaction { t ->
            val stored = t.get(index().document(key))
            val write = stored.getBoolean("deleted") != true && shouldWrite(
                stored.getString("deviceId"), stored.progress(), deviceId, progress,
                createdHere = match.originDeviceId == deviceId
            )
            if (write) {
                t.set(index().document(key), summary)
                t.set(data().document(key), mapOf("payload" to payload, "updatedAt" to FieldValue.serverTimestamp()))
            }
            write
        }.await()
    }

    // ---------- Matches other phones already put in the cloud ----------

    /** Prefix of "deviceId" for entries made by [collect] instead of by the phone itself. */
    private const val COLLECTED = "cloud:"

    /**
     * Run on an Admin's phone. App versions from before this archive don't write to it, but they do
     * mirror every match they score to liveMatches (and Admins / Managers share theirs in
     * team_matches). This copies whatever the archive lacks from there, so the Admin sees those
     * matches without the other phones being updated.
     *
     * [since]: only look at what changed after this time; null = everything. Throws when offline.
     * Returns how many matches were added or updated.
     */
    suspend fun collect(since: Long?, memberName: (mobile: String) -> String): Int {
        val team = db().collection("team_matches")
            .let { c -> if (since == null) c.get(Source.SERVER) else c.whereGreaterThan("updatedAtMillis", since).get(Source.SERVER) }
            .await().documents.map { Found(it, it.getLong("updatedAtMillis") ?: 0L, it.getString("publishedBy").orEmpty()) }
        val live = db().collection("liveMatches")
            .let { c -> if (since == null) c.get(Source.SERVER) else c.whereGreaterThan("updatedAt", Date(since)).get(Source.SERVER) }
            .await().documents.map { Found(it, it.getTimestamp("updatedAt")?.toDate()?.time ?: 0L, "") }

        val stored = versions().associateBy { it.key }.toMutableMap()
        // Uploaded before the index said how complete a copy is: look inside, once per copy.
        stored.values.filter { !it.deleted && !it.checked }.forEach { v ->
            val p = fetch(v.key)?.let { AllMatchesMerger.progressOf(it) } ?: return@forEach
            stored[v.key] = v.copy(progress = p, checked = true)
            index().document(v.key).set(
                mapOf("balls" to p.balls, "consistent" to p.consistent), SetOptions.merge()
            ).await()
        }
        // The copy that is furthest on wins when several places have the same match.
        val best = mutableMapOf<String, Pair<Found, BackupSnapshot>>()
        (team + live).forEach { found ->
            val snap = found.doc.getString("payload")
                ?.let { runCatching { BackupSerializer.fromJson(it) }.getOrNull() } ?: return@forEach
            val m = snap.matches.firstOrNull() ?: return@forEach
            if (snap.ballEvents.isEmpty()) return@forEach
            val key = TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)
            val known = best[key]?.second?.let { AllMatchesMerger.progressOf(it) }
                ?: stored[key]?.progress
            if (stored[key]?.deleted != true && (known == null || AllMatchesMerger.progressOf(snap).isAheadOf(known))) {
                best[key] = found to snap
            }
        }
        best.forEach { (key, value) ->
            val (found, snap) = value
            val mobile = found.publishedBy.takeIf { UserProfileStore.isValidMobile(it) }.orEmpty()
            upload(
                key, snap, COLLECTED + found.doc.id,
                UserProfileStore.Profile(if (mobile.isBlank()) "" else memberName(mobile), mobile, ""),
                phoneModel = "older app version",
                updatedAt = found.updatedAt.takeIf { it > 0 } ?: System.currentTimeMillis()
            )
        }
        return best.size
    }

    private class Found(val doc: DocumentSnapshot, val updatedAt: Long, val publishedBy: String)

    /** True when another phone has already uploaded a copy that is further on than [lastBall]. */
    suspend fun hasNewer(key: String, lastBall: Long, deviceId: String): Boolean {
        val doc = index().document(key).get().await()
        return doc.exists() && doc.getString("deviceId") != deviceId && (doc.getLong("lastBallAt") ?: 0L) > lastBall
    }

    fun listen(onUpdate: (List<Entry>) -> Unit, onError: (Exception) -> Unit): ListenerRegistration =
        index().addSnapshotListener { snap, error ->
            if (error != null) { onError(error); return@addSnapshotListener }
            if (snap == null) return@addSnapshotListener
            onUpdate(snap.documents.mapNotNull { it.toEntry() }.sortedByDescending { it.createdAt })
        }

    /** How far a match is, for the live list (stats/LivePicker.kt). */
    data class Status(
        val key: String,
        val deleted: Boolean,
        val isCompleted: Boolean,
        val innings: List<CloudSync.LiveInnings>,
        /** Phone the copy is from; blank when an Admin's phone collected it. */
        val deviceId: String,
        /** Live code it was collected from; blank otherwise. */
        val liveCode: String,
        val updatedAtMs: Long
    )

    /** Follows only the matches in [keys] (at most 30 at a time, a Firestore limit). */
    fun listenStatus(keys: Set<String>, onUpdate: (List<Status>) -> Unit, onError: (Exception) -> Unit): ListenerRegistration =
        index().whereIn(FieldPath.documentId(), keys.sortedDescending().take(30)).addSnapshotListener { snap, error ->
            if (error != null) { onError(error); return@addSnapshotListener }
            if (snap == null) return@addSnapshotListener
            onUpdate(snap.documents.map { d ->
                val from = d.getString("deviceId").orEmpty()
                val collected = from.startsWith(COLLECTED)
                Status(
                    key = d.id,
                    deleted = d.getBoolean("deleted") ?: false,
                    isCompleted = d.getBoolean("isCompleted") ?: false,
                    innings = d.liveInnings(),
                    deviceId = if (collected) "" else from,
                    liveCode = if (collected) from.removePrefix(COLLECTED) else "",
                    updatedAtMs = d.getLong("updatedAtMillis") ?: 0L
                )
            })
        }

    suspend fun fetch(key: String): BackupSnapshot? =
        payload(key)?.let { json -> withContext(Dispatchers.Default) { BackupSerializer.fromJson(json) } }

    /** The full match as JSON, exactly as stored. */
    suspend fun payload(key: String): String? = data().document(key).get().await().getString("payload")

    data class Version(
        val key: String,
        val updatedAt: Long,
        val progress: AllMatchesMerger.Progress,
        /** False = from an app version that didn't say yet how complete the copy is. */
        val checked: Boolean,
        val deleted: Boolean
    )

    private fun DocumentSnapshot.progress() = AllMatchesMerger.Progress(
        lastBallAt = getLong("lastBallAt") ?: 0L,
        completed = getBoolean("isCompleted") ?: false,
        consistent = getBoolean("consistent") ?: true,
        balls = getLong("balls")?.toInt() ?: 0
    )

    /** What the archive holds right now. Asks the server, so it fails (not "empty") when offline. */
    suspend fun versions(): List<Version> = index().get(Source.SERVER).await().documents.map {
        Version(
            key = it.id,
            updatedAt = it.getLong("updatedAtMillis") ?: 0L,
            progress = it.progress(),
            checked = it.getLong("balls") != null,
            deleted = it.getBoolean("deleted") ?: false
        )
    }

    /** Leaves a "deleted" marker so a phone that still has the match can't bring it back. */
    suspend fun delete(key: String) {
        index().document(key).set(mapOf("deleted" to true, "updatedAt" to FieldValue.serverTimestamp())).await()
        data().document(key).delete().await()
    }

    @Suppress("UNCHECKED_CAST")
    private fun DocumentSnapshot.liveInnings(): List<CloudSync.LiveInnings> = (get("innings") as? List<Map<String, Any?>>).orEmpty().map {
        CloudSync.LiveInnings(
            number = (it["number"] as? Number)?.toInt() ?: 1,
            team = it["team"] as? String ?: "",
            runs = (it["runs"] as? Number)?.toInt() ?: 0,
            wickets = (it["wickets"] as? Number)?.toInt() ?: 0,
            overs = it["overs"] as? String ?: "0.0",
            isSuperOver = it["superOver"] as? Boolean ?: false
        )
    }

    private fun DocumentSnapshot.toEntry(): Entry? {
        val a = getString("teamA") ?: return null // also skips "deleted" markers
        val b = getString("teamB") ?: return null
        return Entry(
            key = id,
            teamA = a,
            teamB = b,
            totalOvers = getLong("totalOvers")?.toInt() ?: 0,
            createdAt = getLong("createdAt") ?: 0L,
            isCompleted = getBoolean("isCompleted") ?: false,
            result = getString("result"),
            innings = liveInnings(),
            isShared = getBoolean("isShared") ?: false,
            enteredBy = getString("enteredBy").orEmpty(),
            uploadedByName = getString("uploadedByName").orEmpty(),
            uploadedByMobile = getString("uploadedByMobile").orEmpty(),
            phoneModel = getString("phoneModel").orEmpty(),
            updatedAtMs = getLong("updatedAtMillis") ?: 0L
        )
    }
}
