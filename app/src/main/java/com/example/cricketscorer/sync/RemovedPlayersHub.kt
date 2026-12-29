package com.example.cricketscorer.sync

import com.example.cricketscorer.stats.RemovedPlayers
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

/**
 * Players an Admin deleted: team_squads/removed_players. Every phone takes them out of its saved
 * teams; without the list, the next phone that shares its teams would bring them back. No
 * "payload", so older app versions and the web page skip it, and no new Firestore rule is needed.
 */
object RemovedPlayersHub {
    private fun ref() = FirebaseFirestore.getInstance().collection("team_squads").document("removed_players")

    data class Book(val version: Long, val players: List<RemovedPlayers.Entry>)

    /** Throws when offline. */
    suspend fun read(): Book = parse(ref().get(Source.SERVER).await())

    suspend fun add(entry: RemovedPlayers.Entry): Book = FirebaseFirestore.getInstance().runTransaction<Book> { t ->
        val old = parse(t.get(ref()))
        val all = old.players.filter { it.key != entry.key } + entry
        val version = maxOf(System.currentTimeMillis(), old.version + 1)
        t.set(
            ref(),
            mapOf(
                "players" to JSONArray(all.map { JSONObject().put("name", it.name).put("team", it.team).put("at", it.at) }).toString(),
                "version" to version
            )
        )
        Book(version, all)
    }.await()

    private fun parse(doc: DocumentSnapshot): Book {
        val list = runCatching { JSONArray(doc.getString("players").orEmpty()) }.getOrNull() ?: JSONArray()
        return Book(
            doc.getLong("version") ?: 0L,
            (0 until list.length()).map { list.getJSONObject(it) }.map { RemovedPlayers.Entry(it.getString("name"), it.getString("team"), it.getLong("at")) }
        )
    }
}
