package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot

/** One player's matches, newest first, with what they did in each ("Match by match"). */
object PlayerMatchLog {

    data class Entry(
        val matchId: Long,
        val playedAt: Long,
        val title: String,
        val result: String,
        /** "45* (32)", or blank when they didn't bat. */
        val batting: String,
        /** "2/15 (3.0)", or blank when they didn't bowl. */
        val bowling: String,
        val fielding: String,
        /** The team they played for when it wasn't their own; else blank. */
        val guestFor: String = ""
    )

    fun build(snapshot: BackupSnapshot, playerKey: String): List<Entry> {
        val inningsByMatch = snapshot.innings.groupBy { it.matchId }
        val ballsByInnings = snapshot.ballEvents.groupBy { it.inningsId }
        return snapshot.matches.sortedByDescending { it.createdAt }.mapNotNull { m ->
            val innings = inningsByMatch[m.matchId].orEmpty()
            val balls = innings.flatMap { ballsByInnings[it.inningsId].orEmpty() }
            val s = PlayerStatsCalculator.computePlayerStats(listOf(m), innings, balls, snapshot.playerMerges, superOvers = false, lineups = snapshot.lineups)
                .firstOrNull { it.playerKey == playerKey } ?: return@mapNotNull null
            val b = s.batting
            val w = s.bowling
            val f = s.fielding
            Entry(
                matchId = m.matchId,
                playedAt = m.createdAt,
                title = "${m.teamAName} vs ${m.teamBName}",
                result = m.resultSummary ?: if (m.isCompleted) "Match completed" else "In progress",
                batting = if (b.innings == 0) "" else "${b.runs}${if (b.notOuts == b.innings) "*" else ""} (${b.ballsFaced})",
                bowling = if (w.ballsBowled == 0 && w.runsConceded == 0) "" else "${w.wickets}/${w.runsConceded} (${w.overs})",
                fielding = listOfNotNull(
                    f.catches.takeIf { it > 0 }?.let { "$it ct" },
                    f.stumpings.takeIf { it > 0 }?.let { "$it st" },
                    f.runOuts.takeIf { it > 0 }?.let { "$it run out" }
                ).joinToString(", "),
                // Own team first, then the one in the match (see computePlayerStats).
                guestFor = if (PlayerIdentity.keyPart(s.team) in listOf(m.teamAName, m.teamBName).map { PlayerIdentity.keyPart(it) } && s.teams.size < 2) ""
                else s.teams.lastOrNull { PlayerIdentity.keyPart(it) != PlayerIdentity.keyPart(s.team) }.orEmpty()
            )
        }
    }
}
