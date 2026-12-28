package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.MatchEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The players of both teams in one match, as selected on "Who's playing?". Null = not selected. */
data class Lineup(val teamA: List<String>? = null, val teamB: List<String>? = null)

/**
 * Who played in a match, also those who only fielded:
 *  1. everyone who batted, bowled or took part in a wicket — always;
 *  2. the team selected for that match (sync/MatchPlayersHub), when there is one: exact;
 *  3. no team selected: the same day's matches of that team fill in ([sameDay]).
 * The squad can't be used: it also holds people who didn't come that day.
 * The web page follows the same rules (autoLineups(), effective() and matchPlayers() in index.html).
 */
object MatchPlayers {

    data class Row(
        val key: String,
        val name: String,
        /** Known from the score, so it can't be unticked. */
        val inScore: Boolean,
        /** In the selected team, or filled in from the same day when no team was selected. */
        val listed: Boolean,
        val rawName: String
    ) {
        val played: Boolean get() = inScore || listed
    }

    /** What the "Who's playing?" list starts with ([auto]) and the team's match before ([last]). */
    data class Suggestion(val auto: Lineup = Lineup(), val last: Lineup = Lineup())

    /** Names in the score of one match for [team], Super Overs left out. */
    private fun namesInScore(innings: List<InningsEntity>, balls: Map<Long, List<BallEventEntity>>, team: String): List<String> {
        val teamKey = PlayerIdentity.keyPart(team)
        val names = mutableListOf<String>()
        innings.filter { !it.isSuperOver }.sortedBy { it.inningsNumber }.forEach { inn ->
            val b = balls[inn.inningsId].orEmpty()
            if (PlayerIdentity.keyPart(inn.battingTeam) == teamKey) {
                b.forEach { names += it.strikerName; if (it.isWicket) names += ScorecardCalculator.dismissedName(it) }
                if (b.isNotEmpty()) { names += inn.strikerName; names += inn.nonStrikerName }
            }
            if (PlayerIdentity.keyPart(inn.bowlingTeam) == teamKey) b.forEach {
                names += it.bowlerName
                if (it.isWicket) { names += it.fielderName; names += it.fielder2Name }
            }
        }
        return names.filter { it.isNotBlank() }
    }

    private class Side(val match: MatchEntity, val team: String, val picked: List<String>?, val inScore: Map<String, String>)

    private class Day(snapshot: BackupSnapshot, picks: Map<Long, Lineup>) {
        val resolver = PlayerMergeResolver(snapshot.playerMerges)
        private val inningsByMatch = snapshot.innings.groupBy { it.matchId }
        private val balls = snapshot.ballEvents.groupBy { it.inningsId }
        private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val matches = snapshot.matches.sortedBy { it.createdAt }
            .map { m -> side(m, m.teamAName, picks[m.matchId]?.teamA) to side(m, m.teamBName, picks[m.matchId]?.teamB) }
        private val byTeam = matches.flatMap { listOf(it.first, it.second) }.groupBy { PlayerIdentity.keyPart(it.team) }

        private fun side(m: MatchEntity, team: String, picked: List<String>?): Side {
            val names = linkedMapOf<String, String>()
            namesInScore(inningsByMatch[m.matchId].orEmpty(), balls, team).filterNot { isPlaceholder(it) }
                .forEach { names.putIfAbsent(resolver.resolve(it, team).key, it) }
            return Side(m, team, picked, names)
        }

        fun ballCount(m: MatchEntity) = inningsByMatch[m.matchId].orEmpty().sumOf { balls[it.inningsId].orEmpty().size }
        private fun day(m: MatchEntity) = dayFormat.format(Date(m.createdAt))

        /** Key -> name of who is in [s] without a selected team, the score of [s] itself left out. */
        fun filledIn(s: Side, other: Side): Map<String, String> {
            val sameDay = byTeam.getValue(PlayerIdentity.keyPart(s.team)).filter { day(it.match) == day(s.match) }
            val index = sameDay.indexOf(s)
            // A team selected earlier that day carries on: whoever was taken off by then has left.
            val from = sameDay.take(index).indexOfLast { it.picked != null }
            val names = linkedMapOf<String, String>()
            if (from >= 0) sameDay[from].picked.orEmpty().forEach { n ->
                if (n.isNotBlank()) names.putIfAbsent(resolver.resolve(n, s.team).key, n)
            }
            sameDay.drop(maxOf(from, 0)).forEach { m -> m.inScore.forEach { (k, n) -> names.putIfAbsent(k, n) } }
            return names.filterKeys { it !in s.inScore && it !in other.inScore }
        }

        /** Everyone in the team's previous match, on whatever day. */
        fun previous(s: Side): List<String>? {
            val all = byTeam.getValue(PlayerIdentity.keyPart(s.team))
            val before = all.getOrNull(all.indexOf(s) - 1) ?: return null
            val pair = matches.first { it.first === before || it.second === before }
            val other = if (pair.first === before) pair.second else pair.first
            return before.inScore.values.toList() + (before.picked ?: filledIn(before, other).values.toList())
        }
    }

    /**
     * Who to count besides the score, by matchId. A false start (under an over and never finished)
     * counts for nobody but those in its score.
     */
    fun effective(snapshot: BackupSnapshot, picks: Map<Long, Lineup>): Map<Long, Lineup> {
        val day = Day(snapshot, picks)
        return day.matches.filter { (a, _) -> a.match.isCompleted || day.ballCount(a.match) >= 6 }.associate { (a, b) ->
            a.match.matchId to Lineup(
                a.picked ?: day.filledIn(a, b).values.toList(),
                b.picked ?: day.filledIn(b, a).values.toList()
            )
        }
    }

    fun suggestion(snapshot: BackupSnapshot, picks: Map<Long, Lineup>, matchId: Long): Suggestion {
        val day = Day(snapshot, picks)
        val (a, b) = day.matches.firstOrNull { it.first.match.matchId == matchId } ?: return Suggestion()
        return Suggestion(
            Lineup(day.filledIn(a, b).values.toList(), day.filledIn(b, a).values.toList()),
            Lineup(day.previous(a), day.previous(b))
        )
    }

    /** Everyone to choose from for one team. [snapshot] holds one match (with squads and merges). */
    fun rows(snapshot: BackupSnapshot, forTeamA: Boolean, picked: Lineup, auto: Lineup): List<Row> {
        val match = snapshot.matches.firstOrNull() ?: return emptyList()
        val team = if (forTeamA) match.teamAName else match.teamBName
        val resolver = PlayerMergeResolver(snapshot.playerMerges)
        val rows = linkedMapOf<String, Row>()
        fun add(raw: String, inScore: Boolean = false, listed: Boolean = false) {
            if (raw.isBlank()) return
            val r = resolver.resolve(raw, team)
            val old = rows[r.key] ?: Row(r.key, r.name, false, false, PlayerIdentity.clean(raw))
            rows[r.key] = old.copy(inScore = old.inScore || inScore, listed = old.listed || listed)
        }
        namesInScore(snapshot.innings.filter { it.matchId == match.matchId }, snapshot.ballEvents.groupBy { it.inningsId }, team)
            .forEach { add(it, inScore = true) }
        val own = if (forTeamA) picked.teamA else picked.teamB
        (own ?: (if (forTeamA) auto.teamA else auto.teamB).orEmpty()).forEach { add(it, listed = true) }
        // Taken off the list, but still there to put back.
        if (own != null) (if (forTeamA) auto.teamA else auto.teamB).orEmpty().forEach { add(it) }

        val squadIds = snapshot.squads
            .filter { PlayerIdentity.keyPart(it.teamName) == PlayerIdentity.keyPart(team) }.map { it.squadId }.toSet()
        snapshot.players.filter { it.squadId in squadIds && !isPlaceholder(it.name) }.forEach { add(it.name) }
        return rows.values.sortedWith(compareBy({ !it.played }, { it.name.lowercase() }))
    }

    private val PLACEHOLDER = Regex("^(Batsman|Bowler) \\d+$")
    private fun isPlaceholder(name: String) = PLACEHOLDER.matches(name.trim())
}
