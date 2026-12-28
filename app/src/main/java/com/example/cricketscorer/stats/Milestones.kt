package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.model.ExtraType

/** What a ball is celebrated for. The first one in this list wins when a ball is several at once. */
enum class Moment(val big: Boolean) {
    HUNDRED(true), HAT_TRICK_WICKETS(true), FIFTY(true), FIVE_WICKETS(true), HAT_TRICK_SIXES(true), HAT_TRICK_FOURS(true),
    WICKET(false), SIX(false), FOUR(false)
}

data class Celebration(val moment: Moment, val title: String, val detail: String, val ballId: Long)

/**
 * Finds the moments worth celebrating, straight from the balls, so every phone that follows the
 * match shows the same ones. The web page has the same rules (index.html, "celebrations").
 */
object Milestones {

    private fun same(a: String, b: String) = PlayerIdentity.keyPart(a) == PlayerIdentity.keyPart(b)
    private fun offBat(b: BallEventEntity) = b.extraType == ExtraType.NONE || b.extraType == ExtraType.NO_BALL
    private fun faced(b: BallEventEntity) = b.extraType != ExtraType.WIDE && b.extraType != ExtraType.PENALTY
    private fun boundary(b: BallEventEntity, runs: Int) = !b.isWicket && offBat(b) && !b.isOverthrow && b.runsScored == runs

    /** [innings]: every ball of one innings, in order. [ball]: the one just bowled. */
    fun of(innings: List<BallEventEntity>, ball: BallEventEntity): Celebration? {
        val upTo = innings.filter { it.ballId <= ball.ballId }
        val batter = ball.strikerName.trim()
        val theirs = upTo.filter { same(it.strikerName, batter) }
        val runs = theirs.filter { offBat(it) }.sumOf { it.runsScored }
        val before = if (offBat(ball)) runs - ball.runsScored else runs
        val balls = theirs.count { faced(it) }
        val batting = "$batter  $runs ($balls)"

        val bowler = ball.bowlerName.trim()
        val bowled = upTo.filter { same(it.bowlerName, bowler) && it.extraType != ExtraType.PENALTY }
        val isWicket = ScorecardCalculator.isBowlerWicket(ball)
        val wickets = bowled.count { ScorecardCalculator.isBowlerWicket(it) }
        /** Three in a row, and again at six in a row. */
        fun threeInARow(list: List<BallEventEntity>, hit: (BallEventEntity) -> Boolean): Boolean {
            val row = list.takeLastWhile(hit).size
            return row > 0 && row % 3 == 0
        }

        fun made(moment: Moment, title: String, detail: String) = Celebration(moment, title, detail, ball.ballId)
        val mark = runs / 50 * 50
        val reached = batter.isNotBlank() && runs / 50 > before / 50
        return when {
            reached && mark >= 100 -> made(Moment.HUNDRED, "$mark!", batting)
            isWicket && threeInARow(bowled) { ScorecardCalculator.isBowlerWicket(it) } ->
                made(Moment.HAT_TRICK_WICKETS, "HAT-TRICK!", "$bowler, 3 wickets in 3 balls")
            reached -> made(Moment.FIFTY, "FIFTY!", batting)
            isWicket && wickets == 5 -> made(Moment.FIVE_WICKETS, "5 WICKETS!", bowler)
            boundary(ball, 6) && threeInARow(theirs.filter { faced(it) }) { boundary(it, 6) } ->
                made(Moment.HAT_TRICK_SIXES, "3 SIXES IN A ROW!", batting)
            boundary(ball, 4) && threeInARow(theirs.filter { faced(it) }) { boundary(it, 4) } ->
                made(Moment.HAT_TRICK_FOURS, "3 FOURS IN A ROW!", batting)
            ball.isWicket -> made(Moment.WICKET, "WICKET", ScorecardCalculator.dismissedName(ball))
            boundary(ball, 6) -> made(Moment.SIX, "SIX", batter)
            boundary(ball, 4) -> made(Moment.FOUR, "FOUR", batter)
            else -> null
        }
    }

    /**
     * Follows a match and says what to celebrate now. The balls already there when it starts, an
     * undone ball, and the same balls arriving twice are never celebrated.
     */
    class Tracker {
        private var seen = -1L
        private var current: Celebration? = null

        /** [balls]: every ball of the match, or null while they are still loading. */
        fun next(balls: List<BallEventEntity>?): Celebration? {
            if (balls == null) return current
            val last = balls.maxOfOrNull { it.ballId } ?: 0L
            when {
                seen < 0 -> seen = last
                last < seen -> current = null // undone
                last > seen -> {
                    val byInnings = balls.sortedBy { it.ballId }.groupBy { it.inningsId }
                    // A phone that was offline can get many balls at once: the best of the last few.
                    current = balls.filter { it.ballId > seen }.sortedBy { it.ballId }.takeLast(6)
                        .mapNotNull { of(byInnings[it.inningsId].orEmpty(), it) }.minByOrNull { it.moment.ordinal }
                    seen = last
                }
            }
            return current
        }
    }
}
