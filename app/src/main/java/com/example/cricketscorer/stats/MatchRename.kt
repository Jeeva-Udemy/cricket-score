package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.InningsEntity

/**
 * "Correct a name" while a match is being scored: the person written as one name was really another.
 * Everything they did in this match, from the first ball, goes to the right name. Other matches
 * are not touched.
 *
 * The right name may be in the innings already, when it was corrected for the later balls only. Then
 * the two are joined, but not when they can't have been one person ([problem]).
 */
object MatchRename {

    private fun key(s: String) = PlayerIdentity.keyPart(s)

    /** Everyone [team] has in the score, in the order they came in. */
    fun names(innings: List<InningsEntity>, balls: Map<Long, List<BallEventEntity>>, team: String): List<String> {
        val all = mutableListOf<String>()
        innings.sortedBy { it.inningsNumber }.forEach { i ->
            val b = balls[i.inningsId].orEmpty().sortedBy { it.ballId }
            if (key(i.battingTeam) == key(team)) {
                b.forEach { all += it.preStrikerName; all += it.preNonStrikerName; all += it.strikerName; if (it.isWicket) all += ScorecardCalculator.dismissedName(it) }
                all += i.strikerName
                all += i.nonStrikerName
            }
            if (key(i.bowlingTeam) == key(team)) {
                b.forEach { all += it.bowlerName; all += it.fielderName; all += it.fielder2Name }
                all += i.currentBowlerName
            }
        }
        return all.filter { it.isNotBlank() && !PLACEHOLDER.matches(it.trim()) }.distinctBy { key(it) }
    }

    /** Why [from] can't have been [to] in this innings; null = it can. */
    fun problem(i: InningsEntity, balls: List<BallEventEntity>, team: String, from: String, to: String): String? {
        if (key(i.battingTeam) != key(team)) return null
        val both = setOf(key(from), key(to))
        fun pair(a: String, b: String) = setOf(key(a), key(b)) == both
        val atCrease = !i.isCompleted && (key(i.strikerName) in both || key(i.nonStrikerName) in both)
        if (pair(i.strikerName, i.nonStrikerName) || balls.any { pair(it.preStrikerName, it.preNonStrikerName) })
            return "$from and $to batted together, so they can't be one player."
        val outs = balls.filter { it.isWicket && key(ScorecardCalculator.dismissedName(it)) in both }
        if (outs.size > 1) return "$from and $to are both out in this innings, so they can't be one player."
        val out = outs.firstOrNull() ?: return null
        val other = both - key(ScorecardCalculator.dismissedName(out))
        // Batting on after being out. Someone who was never in the innings isn't found here.
        val later = balls.any { it.ballId > out.ballId && (key(it.strikerName) in both || key(it.preStrikerName) in both || key(it.preNonStrikerName) in both) }
        val cameIn = atCrease && (key(i.strikerName) in other || key(i.nonStrikerName) in other)
        return if (later || cameIn) "One of them was out before the other batted, so $from and $to can't be one player." else null
    }

    fun apply(i: InningsEntity, team: String, from: String, to: String): InningsEntity {
        val n = renamer(from, to)
        var x = i
        if (key(i.battingTeam) == key(team)) x = x.copy(strikerName = n(x.strikerName), nonStrikerName = n(x.nonStrikerName))
        if (key(i.bowlingTeam) == key(team)) x = x.copy(currentBowlerName = n(x.currentBowlerName))
        return x
    }

    /** [b] is a ball of innings [i]. */
    fun apply(i: InningsEntity, b: BallEventEntity, team: String, from: String, to: String): BallEventEntity {
        val n = renamer(from, to)
        var x = b
        if (key(i.battingTeam) == key(team)) x = x.copy(
            strikerName = n(x.strikerName), dismissedPlayerName = n(x.dismissedPlayerName),
            preStrikerName = n(x.preStrikerName), preNonStrikerName = n(x.preNonStrikerName)
        )
        if (key(i.bowlingTeam) == key(team)) x = x.copy(
            bowlerName = n(x.bowlerName), fielderName = n(x.fielderName), fielder2Name = n(x.fielder2Name)
        )
        return x
    }

    /** The chosen team with the right name, once. */
    fun apply(names: List<String>, from: String, to: String): List<String> = names.map(renamer(from, to)).distinctBy { key(it) }

    private fun renamer(from: String, to: String): (String) -> String {
        val wrong = key(from)
        val right = NameCase.of(to)
        return { if (key(it) == wrong) right else it }
    }

    private val PLACEHOLDER = Regex("^(Batsman|Bowler) \\d+$")
}
