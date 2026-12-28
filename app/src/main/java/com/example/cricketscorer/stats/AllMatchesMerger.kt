package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.MatchEntity

/**
 * Combines this phone's matches with the matches of all other phones for Player Stats,
 * Rankings, the Dashboard and Player Profiles. Every match counts once, however many phones have
 * a copy, using the copy that is furthest on. Only in memory: nothing is written to the database.
 */
object AllMatchesMerger {

    /**
     * How good a copy of a match is. The web page uses the same order (rank() in index.html):
     * later last ball > completed > balls add up to the score ([consistent]) > more balls.
     */
    data class Progress(
        val lastBallAt: Long, val completed: Boolean, val consistent: Boolean = true, val balls: Int = 0
    ) {
        fun isAheadOf(other: Progress): Boolean = ORDER.compare(this, other) > 0
    }

    private val ORDER = compareBy<Progress>({ it.lastBallAt }, { it.completed }, { it.consistent }, { it.balls })

    fun progressOf(completed: Boolean, innings: List<InningsEntity>, balls: List<BallEventEntity>): Progress {
        val byInnings = balls.groupBy { it.inningsId }
        return Progress(
            lastBallAt = balls.maxOfOrNull { it.timestamp } ?: 0L,
            completed = completed,
            consistent = innings.all { i ->
                val b = byInnings[i.inningsId].orEmpty()
                if (b.isEmpty()) i.totalRuns == 0
                else b.sumOf { it.runsScored + it.extraRuns } == i.totalRuns && b.count { it.isWicket } == i.wickets
            },
            balls = balls.size
        )
    }

    /** Progress of a snapshot that holds one match. */
    fun progressOf(s: BackupSnapshot): Progress =
        progressOf(s.matches.firstOrNull()?.isCompleted == true, s.innings, s.ballEvents)

    /** Best copy of every match in [snapshot]: key -> its id and progress. */
    private fun best(snapshot: BackupSnapshot, keyOf: (MatchEntity) -> String): Map<String, Pair<Long, Progress>> {
        val ballsByInnings = snapshot.ballEvents.groupBy { it.inningsId }
        val inningsByMatch = snapshot.innings.groupBy { it.matchId }
        val result = mutableMapOf<String, Pair<Long, Progress>>()
        snapshot.matches.forEach { m ->
            val innings = inningsByMatch[m.matchId].orEmpty()
            val p = progressOf(m.isCompleted, innings, innings.flatMap { ballsByInnings[it.inningsId].orEmpty() })
            val known = result[keyOf(m)]
            if (known == null || p.isAheadOf(known.second)) result[keyOf(m)] = m.matchId to p
        }
        return result
    }

    fun progressByKey(snapshot: BackupSnapshot, keyOf: (MatchEntity) -> String): Map<String, Progress> =
        best(snapshot, keyOf).mapValues { it.value.second }

    /**
     * [cloud]: match key -> that match from the all-phones archive. [deleted]: keys an Admin
     * deleted for everyone; left out even if this phone still has them, so that all phones show
     * the same numbers. Matches without a single ball are left out as well.
     */
    fun merge(
        local: BackupSnapshot,
        cloud: Map<String, BackupSnapshot>,
        deleted: Set<String>,
        keyOf: (MatchEntity) -> String
    ): BackupSnapshot {
        val mineByKey = best(local, keyOf)
        val newer = cloud.filter { (key, snap) ->
            val mine = mineByKey[key]?.second
            val theirs = progressByKey(snap, keyOf)[key]
            key !in deleted && theirs != null && (mine == null || theirs.isAheadOf(mine))
        }
        val matches = local.matches
            .filter {
                val k = keyOf(it)
                k !in deleted && k !in newer && mineByKey[k]?.let { b -> b.first == it.matchId && b.second.balls > 0 } == true
            }.toMutableList()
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
        // Always the same order, so that ties (equal runs, ...) come out alike on every phone and
        // on the web page.
        return local.copy(
            matches = matches.sortedWith(compareBy({ it.createdAt }, { keyOf(it) })),
            innings = innings,
            ballEvents = balls
        )
    }
}
