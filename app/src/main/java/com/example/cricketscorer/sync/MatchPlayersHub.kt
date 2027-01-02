package com.example.cricketscorer.sync

import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.NameCase
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

/**
 * The teams selected on "Who's playing?" (see stats/MatchPlayers), for all matches in one document:
 * team_squads/match_players, fields matches.{matchKey}.a / .b = everyone in team A / B.
 * In team_squads because the Firestore rules already allow that; without a "payload" older app
 * versions skip it. Firestore keeps a copy on the phone, so it also works offline.
 */
object MatchPlayersHub {
    private fun ref() = FirebaseFirestore.getInstance().collection("team_squads").document("match_players")

    /** What this phone knows right now, by match key. No network. */
    suspend fun cached(): Map<String, Lineup> =
        runCatching { parse(ref().get(Source.CACHE).await()) }.getOrDefault(emptyMap())

    /** Gets the newest list; throws when offline. */
    suspend fun refresh() { ref().get(Source.SERVER).await() }

    /** Saves the teams of one match. In [cached] at once; the upload follows when there is internet. */
    fun save(matchKey: String, teamA: List<String>?, teamB: List<String>?): Task<Void> = ref().set(
        mapOf("matches" to mapOf(matchKey to listOfNotNull(teamA?.let { "a" to tidy(it) }, teamB?.let { "b" to tidy(it) }).toMap())), SetOptions.merge()
    )

    private fun tidy(names: List<String>) = names.map { NameCase.of(it) }.distinct()

    private fun parse(doc: DocumentSnapshot): Map<String, Lineup> =
        (doc.get("matches") as? Map<*, *>).orEmpty().entries.associate { (key, value) ->
            fun names(side: String) = ((value as? Map<*, *>)?.get(side) as? List<*>)?.mapNotNull { it as? String }?.let { tidy(it) }
            key.toString() to Lineup(names("a"), names("b"))
        }
}
