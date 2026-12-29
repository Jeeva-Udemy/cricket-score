package com.example.cricketscorer.sync

import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.stats.MergeBook
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one "Merge players" list everyone shares: team_squads/player_merges. It has the same
 * "payload" as the other documents there, so older app versions pick the merges up too, and no
 * new Firestore rule is needed. The rules are in [MergeBook].
 */
object PlayerMergeHub {
    private fun ref() = FirebaseFirestore.getInstance().collection("team_squads").document("player_merges")

    suspend fun isStarted(): Boolean = ref().get(Source.SERVER).await().exists()

    /**
     * Brings the shared list up to date and returns it; null = there is none. Only an Admin / Manager
     * ([canMerge]) starts the list. Anyone may add to it: choosing a guest for a match, or renaming
     * their own profile, is for everyone.
     */
    suspend fun sync(
        local: List<PlayerMergeEntity>, reverts: List<MergeBook.Revert>, canMerge: Boolean
    ): MergeBook.Shared? {
        if (!canMerge) {
            val shared = read(ref().get(Source.SERVER).await()) ?: return null
            val result = MergeBook.combine(local, reverts, shared, false, System.currentTimeMillis())
            if (sameContent(shared, result)) return result
        }
        return FirebaseFirestore.getInstance().runTransaction<MergeBook.Shared> { t ->
            val shared = read(t.get(ref()))
            val result = MergeBook.combine(local, reverts, shared, canMerge, System.currentTimeMillis())
            if (shared == null || !sameContent(shared, result)) {
                t.set(
                    ref(),
                    mapOf(
                        "payload" to BackupSerializer.toJson(
                            BackupSnapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), result.merges)
                        ),
                        "reverts" to JSONArray(result.reverts.map {
                            JSONObject().put("fromName", it.fromName).put("fromTeam", it.fromTeam)
                                .put("toName", it.toName).put("toTeam", it.toTeam).put("at", it.at)
                        }).toString(),
                        "since" to result.since,
                        "updatedAtMillis" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            result
        }.await()
    }

    private fun sameContent(a: MergeBook.Shared, b: MergeBook.Shared): Boolean =
        a.merges.map { MergeBook.idOf(it) to it.createdAt }.toSet() == b.merges.map { MergeBook.idOf(it) to it.createdAt }.toSet() &&
            a.reverts.toSet() == b.reverts.toSet()

    private fun read(doc: DocumentSnapshot): MergeBook.Shared? {
        if (!doc.exists()) return null
        val payload = doc.getString("payload") ?: return null
        return MergeBook.Shared(
            merges = BackupSerializer.fromJson(payload).playerMerges,
            reverts = parseReverts(doc.getString("reverts").orEmpty()),
            since = doc.getLong("since") ?: 0L
        )
    }

    fun parseReverts(json: String): List<MergeBook.Revert> {
        val list = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until list.length()).map { list.getJSONObject(it) }.map {
            MergeBook.Revert(
                it.optString("fromName"), it.optString("fromTeam"),
                it.optString("toName"), it.optString("toTeam"), it.optLong("at", 0L)
            )
        }
    }
}
