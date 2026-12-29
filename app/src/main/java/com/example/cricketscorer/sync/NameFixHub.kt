package com.example.cricketscorer.sync

import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.NameFixer
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

/**
 * Corrected player names in Firestore (see [NameFixer]).
 *
 * team_squads/name_fixes holds the list; every phone applies it to its own matches, so a phone that
 * still has the old names doesn't keep them. It has no "payload", which older app versions and the
 * web page therefore skip, and needs no new Firestore rule. The Admin's phone also rewrites the
 * copies in the cloud: match_archive, team_matches, liveMatches, the saved and the selected teams.
 */
object NameFixHub {
    private fun db() = FirebaseFirestore.getInstance()
    private fun squads() = db().collection("team_squads")
    private fun ref() = squads().document("name_fixes")
    private val NOT_SQUADS = setOf("name_fixes", "player_merges", "match_players", "removed_players", "app_channel")

    data class Book(val version: Long, val fixes: List<NameFixer.Fix>)

    /** Throws when offline. */
    suspend fun read(): Book = parse(ref().get(Source.SERVER).await())

    /** Adds [fixes] to the shared list and returns all of it. */
    suspend fun add(fixes: List<NameFixer.Fix>): Book = db().runTransaction<Book> { t ->
        val old = parse(t.get(ref()))
        val all = (old.fixes + fixes).groupBy { listOf(it.team, it.from, it.to).joinToString("|").lowercase() }
            .map { (_, same) -> same.maxBy { it.at } }.sortedBy { it.at }
        val version = maxOf(System.currentTimeMillis(), old.version + 1)
        t.set(
            ref(),
            mapOf(
                "fixes" to JSONArray(all.map {
                    JSONObject().put("team", it.team).put("from", it.from).put("to", it.to).put("at", it.at)
                }).toString(),
                "version" to version
            )
        )
        Book(version, all)
    }.await()

    private fun parse(doc: DocumentSnapshot): Book {
        val list = runCatching { JSONArray(doc.getString("fixes").orEmpty()) }.getOrNull()
        return Book(
            doc.getLong("version") ?: 0L,
            (0 until (list?.length() ?: 0)).map { list!!.getJSONObject(it) }
                .map { NameFixer.Fix(it.getString("team"), it.getString("from"), it.getString("to"), it.getLong("at")) }
        )
    }

    private fun keyOf(m: MatchEntity) = TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)

    /** Every cloud copy of one match, all or none. Throws when offline. */
    suspend fun rewriteMatch(key: String, fixes: List<NameFixer.Fix>, deviceId: String) {
        val index = db().collection("match_index").document(key)
        val archive = db().collection("match_archive").document(key)
        val team = db().collection("team_matches").document(key)
        db().runTransaction<Boolean> { t ->
            // All reads come before the first write.
            fun match(doc: DocumentSnapshot) = doc.getString("payload")
                ?.let { runCatching { BackupSerializer.fromJson(it) }.getOrNull() }
                ?.takeIf { s -> s.matches.firstOrNull()?.let { keyOf(it) } == key }
            val archived = match(t.get(archive))
            val shared = match(t.get(team))
            // A shared code may be playing another match by now; match() leaves that one alone.
            val live = listOfNotNull(archived, shared).flatMap { s -> s.matches.flatMap { listOf(it.liveCode, it.shareCode) } }
                .filterNotNull().filter { it.isNotBlank() && !TestMode.isTestCode(it) }.distinct()
                .map { db().collection("liveMatches").document(it) }
                .mapNotNull { r -> match(t.get(r))?.let { r to it } }

            val now = System.currentTimeMillis()
            fun changed(s: BackupSnapshot?) =
                s?.let { old -> NameFixer.apply(old, fixes).takeIf { it != old } }?.let { BackupSerializer.toJson(it) }
            changed(archived)?.let {
                t.update(archive, mapOf("payload" to it, "updatedAt" to FieldValue.serverTimestamp()))
                // The new time makes every phone fetch it again. The new owner keeps the phone that
                // uploaded the old names from putting them back; a longer score still replaces it.
                t.set(index, mapOf("updatedAtMillis" to now, "deviceId" to "names:$deviceId"), SetOptions.merge())
            }
            changed(shared)?.let {
                t.update(team, mapOf("payload" to it, "updatedAtMillis" to now, "updatedAt" to FieldValue.serverTimestamp()))
            }
            live.forEach { (r, snapshot) ->
                changed(snapshot)?.let {
                    t.update(r, mapOf("payload" to it, "updatedAt" to FieldValue.serverTimestamp(), "updatedBy" to "names:$deviceId"))
                }
            }
            true
        }.await()
    }

    /** The saved teams every Admin / Manager phone has shared. */
    suspend fun rewriteSquads(fixes: List<NameFixer.Fix>) = changeSquads { NameFixer.apply(it, fixes) }

    suspend fun changeSquads(change: (BackupSnapshot) -> BackupSnapshot) {
        squads().get(Source.SERVER).await().documents.filter { it.id !in NOT_SQUADS }.forEach { doc ->
            db().runTransaction<Boolean> { t ->
                val old = t.get(doc.reference).getString("payload")?.let { runCatching { BackupSerializer.fromJson(it) }.getOrNull() }
                val new = old?.let(change)
                if (new != null && new != old) t.update(
                    doc.reference,
                    mapOf(
                        "payload" to BackupSerializer.toJson(new), "updatedAtMillis" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                true
            }.await()
        }
    }

    /** The teams selected on "Who's playing?". [matches]: match key -> match. */
    suspend fun rewriteLineups(fixes: List<NameFixer.Fix>, matches: Map<String, MatchEntity>) {
        MatchPlayersHub.refresh()
        MatchPlayersHub.cached().forEach { (key, old) ->
            val new: Lineup = matches[key]?.let { NameFixer.applyToLineup(it, old, fixes) } ?: return@forEach
            if (new != old) MatchPlayersHub.save(key, new.teamA, new.teamB).await()
        }
    }
}
