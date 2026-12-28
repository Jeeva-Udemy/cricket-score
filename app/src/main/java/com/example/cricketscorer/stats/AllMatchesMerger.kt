package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.MatchEntity

/**
 * Combines this phone's matches with the matches of all other phones for Player Stats,
 * Rankings, the Dashboard and Player Profiles. Every match counts once, however many phones have
 * a copy, using the copy that is furthest on. Only in memory: nothing is written to the database.
 */
object AllMatchesMerger {

    /** How far a copy of a match has got. */
    data class Progress(val lastBallAt: Long, val completed: Boolean) {
        fun isAheadOf(other: Progress): Boolean =
            lastBallAt > other.lastBallAt || (lastBallAt == other.lastBallAt && completed && !other.completed)
    }

    fun progressByKey(snapshot: BackupSnapshot, keyOf: (MatchEntity) -> String): Map<String, Progress> {
        val lastBallByInnings = snapshot.ballEvents.groupingBy { it.inningsId }
            .fold(0L) { last, ball -> maxOf(last, ball.timestamp) }
        val inningsByMatch = snapshot.innings.groupBy { it.matchId }
        val result = mutableMapOf<String, Progress>()
        snapshot.matches.forEach { m ->
            val last = inningsByMatch[m.matchId].orEmpty().maxOfOrNull { lastBallByInnings[it.inningsId] ?: 0L } ?: 0L
            val p = Progress(last, m.isCompleted)
            val known = result[keyOf(m)]
            if (known == null || p.isAheadOf(known)) result[keyOf(m)] = p
        }
        return result
    }

    /**
     * [cloud]: match key -> that match from the all-phones archive. [deleted]: keys an Admin
     * deleted for everyone; left out even if this phone still has them, so that all phones show
     * the same numbers.
     */
    fun merge(
        local: BackupSnapshot,
        cloud: Map<String, BackupSnapshot>,
        deleted: Set<String>,
        keyOf: (MatchEntity) -> String
    ): BackupSnapshot {
        val localProgress = progressByKey(local, keyOf)
        val newer = cloud.filter { (key, snap) ->
            val mine = localProgress[key]
            val theirs = progressByKey(snap, keyOf)[key]
            key !in deleted && theirs != null && (mine == null || theirs.isAheadOf(mine))
        }
        val matches = local.matches
            .filter { val k = keyOf(it); k !in deleted && k !in newer }
            .distinctBy(keyOf).toMutableList()
        val keptMatches = matches.map { it.matchId }.toSet()
        val innings = local.innings.filter { it.matchId in keptMatches }.toMutableList()
        val keptInnings = innings.map { it.inningsId }.toSet()
        val balls = local.ballEvents.filter { it.inningsId in keptInnings }.toMutableList()

        // Phones number their rows independently, so ids from different phones can be equal.
        // Fresh negative ids, handed out in ball order, can't clash with anything local.
        var nextId = Long.MIN_VALUE
        newer.values.forEach { snap ->
            snap.matches.take(1).forEach { m ->
                val matchId = nextId++
                matches += m.copy(matchId = matchId)
                snap.innings.filter { it.matchId == m.matchId }.sortedBy { it.inningsNumber }.forEach { inn ->
                    val inningsId = nextId++
                    innings += inn.copy(inningsId = inningsId, matchId = matchId)
                    snap.ballEvents.filter { it.inningsId == inn.inningsId }.sortedBy { it.ballId }
                        .forEach { balls += it.copy(ballId = nextId++, inningsId = inningsId) }
                }
            }
        }
        return local.copy(matches = matches, innings = innings, ballEvents = balls)
    }
}
