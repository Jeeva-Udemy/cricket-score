package com.example.cricketscorer.stats

import androidx.compose.runtime.Immutable
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Scores and Player of the Match for the match lists (Home, Match History, Shared Match). */
@Immutable
data class MatchCard(
    val scores: List<Score> = emptyList(),
    val playerOfTheMatch: PlayerStatsCalculator.PlayerAward? = null
) {
    @Immutable
    data class Score(val team: String, val runs: Int, val wickets: Int, val overs: String, val isSuperOver: Boolean)
}

/**
 * A finished match is read once and then remembered while the app is open, so scrolling a list
 * never reads it again. The key holds everything that can change the card (an Undo, a renamed or
 * merged player), and unfinished matches are always read fresh.
 */
object MatchCards {
    private data class Key(val match: MatchEntity, val merges: Int)

    private val cache = ConcurrentHashMap<Key, MatchCard>()

    @Volatile private var lastMerges: Int? = null

    /** The card of a finished match when it is ready already; no waiting. */
    fun ready(match: MatchEntity): MatchCard? = lastMerges?.let { cache[Key(match, it)] }

    suspend fun load(repository: CricketRepository, match: MatchEntity): MatchCard {
        val merges = repository.getPlayerMerges()
        val key = Key(match, merges.hashCode())
        lastMerges = key.merges
        if (match.isCompleted) cache[key]?.let { return it }
        val snapshot = repository.getSnapshotForMatch(match.matchId)
        return withContext(Dispatchers.Default) {
            MatchCard(
                scores = snapshot.innings.sortedBy { it.inningsNumber }.map {
                    MatchCard.Score(it.battingTeam, it.totalRuns, it.wickets, "${it.completedOvers}.${it.ballsThisOver}", it.isSuperOver)
                },
                playerOfTheMatch = if (!match.isCompleted) null
                else PlayerStatsCalculator.computePlayerOfTheMatch(match, snapshot.innings, snapshot.ballEvents, merges)
            )
        }.also { if (match.isCompleted) cache[key] = it }
    }
}
