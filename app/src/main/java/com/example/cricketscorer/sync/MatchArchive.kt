package com.example.cricketscorer.sync

import android.os.Build
import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.UserProfileStore
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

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
        storedDevice: String?, storedLastBall: Long, storedCompleted: Boolean,
        myDevice: String, myLastBall: Long, myCompleted: Boolean
    ): Boolean = storedDevice == null || storedDevice == myDevice ||
        myLastBall > storedLastBall || (myCompleted && !storedCompleted && myLastBall >= storedLastBall)

    suspend fun upload(
        key: String,
        snapshot: BackupSnapshot,
        deviceId: String,
        profile: UserProfileStore.Profile
    ) {
        val match = snapshot.matches.firstOrNull() ?: return
        val lastBall = lastBallAt(snapshot)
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
            "phoneModel" to "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            "deviceId" to deviceId,
            "lastBallAt" to lastBall,
            "updatedAtMillis" to System.currentTimeMillis(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        val payload = BackupSerializer.toJson(snapshot)
        db().runTransaction { t ->
            val stored = t.get(index().document(key))
            val write = stored.getBoolean("deleted") != true && shouldWrite(
                stored.getString("deviceId"), stored.getLong("lastBallAt") ?: 0L,
                stored.getBoolean("isCompleted") ?: false, deviceId, lastBall, match.isCompleted
            )
            if (write) {
                t.set(index().document(key), summary)
                t.set(data().document(key), mapOf("payload" to payload, "updatedAt" to FieldValue.serverTimestamp()))
            }
            write
        }.await()
    }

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

    suspend fun fetch(key: String): BackupSnapshot? = payload(key)?.let { BackupSerializer.fromJson(it) }

    /** The full match as JSON, exactly as stored. */
    suspend fun payload(key: String): String? = data().document(key).get().await().getString("payload")

    data class Version(
        val key: String,
        val updatedAt: Long,
        val lastBallAt: Long,
        val completed: Boolean,
        val deleted: Boolean
    )

    /** What the archive holds right now. Asks the server, so it fails (not "empty") when offline. */
    suspend fun versions(): List<Version> = index().get(Source.SERVER).await().documents.map {
        Version(
            key = it.id,
            updatedAt = it.getLong("updatedAtMillis") ?: 0L,
            lastBallAt = it.getLong("lastBallAt") ?: 0L,
            completed = it.getBoolean("isCompleted") ?: false,
            deleted = it.getBoolean("deleted") ?: false
        )
    }

    /** Leaves a "deleted" marker so a phone that still has the match can't bring it back. */
    suspend fun delete(key: String) {
        index().document(key).set(mapOf("deleted" to true, "updatedAt" to FieldValue.serverTimestamp())).await()
        data().document(key).delete().await()
    }

    @Suppress("UNCHECKED_CAST")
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
            innings = (get("innings") as? List<Map<String, Any?>>).orEmpty().map {
                CloudSync.LiveInnings(
                    number = (it["number"] as? Number)?.toInt() ?: 1,
                    team = it["team"] as? String ?: "",
                    runs = (it["runs"] as? Number)?.toInt() ?: 0,
                    wickets = (it["wickets"] as? Number)?.toInt() ?: 0,
                    overs = it["overs"] as? String ?: "0.0",
                    isSuperOver = it["superOver"] as? Boolean ?: false
                )
            },
            isShared = getBoolean("isShared") ?: false,
            enteredBy = getString("enteredBy").orEmpty(),
            uploadedByName = getString("uploadedByName").orEmpty(),
            uploadedByMobile = getString("uploadedByMobile").orEmpty(),
            phoneModel = getString("phoneModel").orEmpty(),
            updatedAtMs = getLong("updatedAtMillis") ?: 0L
        )
    }
}
